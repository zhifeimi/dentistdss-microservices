package press.mizhifei.dentist.appointment.service;

import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.springframework.security.access.AccessDeniedException;
import tools.jackson.databind.json.JsonMapper;
import press.mizhifei.dentist.appointment.client.ClinicClosureResponse;
import press.mizhifei.dentist.appointment.client.ClinicDentistResponse;
import press.mizhifei.dentist.appointment.client.ClinicServiceClient;
import press.mizhifei.dentist.appointment.dto.ApiResponse;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityRequest;
import press.mizhifei.dentist.appointment.dto.DentistAvailabilityResponse;
import press.mizhifei.dentist.appointment.exception.AppointmentConflictException;
import press.mizhifei.dentist.appointment.exception.AppointmentDependencyUnavailableException;
import press.mizhifei.dentist.appointment.exception.AppointmentNotFoundException;
import press.mizhifei.dentist.appointment.exception.InvalidAppointmentRequestException;
import press.mizhifei.dentist.appointment.model.Appointment;
import press.mizhifei.dentist.appointment.model.AppointmentStatus;
import press.mizhifei.dentist.appointment.model.DentistAvailability;
import press.mizhifei.dentist.appointment.repository.AppointmentRepository;
import press.mizhifei.dentist.appointment.repository.DentistAvailabilityRepository;
import press.mizhifei.dentist.appointment.security.AppointmentActor;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DentistAvailabilityServiceTest {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final Clock FIXED_CLOCK = Clock.fixed(
            LocalDateTime.of(2026, 12, 7, 9, 0).atZone(ZONE).toInstant(),
            ZONE);

    private DentistAvailabilityRepository availabilityRepository;
    private AppointmentRepository appointmentRepository;
    private ClinicServiceClient clinicServiceClient;
    private DentistAvailabilityService service;

    @BeforeEach
    void setUp() {
        availabilityRepository = mock(DentistAvailabilityRepository.class);
        appointmentRepository = mock(AppointmentRepository.class);
        clinicServiceClient = mock(ClinicServiceClient.class);
        service = new DentistAvailabilityService(
                availabilityRepository,
                appointmentRepository,
                clinicServiceClient,
                FIXED_CLOCK,
                JsonMapper.builder().build());

        when(clinicServiceClient.getClosures(any(), any(), any()))
                .thenReturn(ApiResponse.success(List.of()));
        when(availabilityRepository.findByDentistIdAndAvailableDate(any(), any()))
                .thenReturn(List.of());
        when(availabilityRepository.saveAll(anyList()))
                .thenAnswer(call -> {
                    @SuppressWarnings("unchecked")
                    List<DentistAvailability> entities = call.getArgument(0);
                    AtomicInteger nextId = new AtomicInteger(1);
                    for (DentistAvailability entity : entities) {
                        if (entity.getId() == null) {
                            entity.setId(nextId.getAndIncrement());
                        }
                    }
                    return entities;
                });
        when(availabilityRepository.save(any(DentistAvailability.class)))
                .thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void dentistCreatesSingleSlotForSelf() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        List<DentistAvailabilityResponse> created = service.create(request, dentistActor(7L, 3L));

        assertEquals(1, created.size());
        DentistAvailabilityResponse slot = created.getFirst();
        assertEquals(7L, slot.dentistId());
        assertEquals(3L, slot.clinicId());
        assertEquals(LocalDate.of(2026, 12, 8), slot.date());
        assertEquals(2, slot.dayOfWeek());
        assertEquals(LocalTime.of(9, 0), slot.startTime());
        assertEquals(LocalTime.of(12, 0), slot.endTime());
        assertFalse(slot.isBlocked());
        assertNull(slot.blockReason());
        assertTrue(slot.isActive());
        assertFalse(slot.isRecurring());
        assertEquals(LocalDate.of(2026, 12, 8), slot.effectiveFrom());
        assertEquals(LocalDate.of(2026, 12, 8), slot.effectiveUntil());

        InOrder order = inOrder(clinicServiceClient, appointmentRepository, availabilityRepository);
        order.verify(appointmentRepository).acquireDentistScheduleLock(7L);
        order.verify(clinicServiceClient).getClosures(3L, "2026-12-08", "2026-12-08");
        order.verify(availabilityRepository).findByDentistIdAndAvailableDate(7L, LocalDate.of(2026, 12, 8));
        order.verify(availabilityRepository).saveAll(anyList());
        verify(clinicServiceClient, never()).getClosure(any(), any());
    }

    @Test
    void createFetchesClosuresOnceAfterTakingLock() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                3,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                true,
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 25));

        List<DentistAvailabilityResponse> created = service.create(request, dentistActor(7L, 3L));

        assertEquals(3, created.size());
        InOrder order = inOrder(clinicServiceClient, appointmentRepository, availabilityRepository);
        order.verify(appointmentRepository).acquireDentistScheduleLock(7L);
        order.verify(clinicServiceClient).getClosures(3L, "2026-12-09", "2026-12-23");
        order.verify(availabilityRepository).saveAll(anyList());
        verify(clinicServiceClient).getClosures(any(), any(), any());
        verify(clinicServiceClient, never()).getClosure(any(), any());
    }

    @ParameterizedTest
    @ValueSource(ints = {405, 500})
    void createUsesDailyClosuresWhenClinicDoesNotSupportRange(int status) {
        LocalDate open = LocalDate.of(2026, 12, 7);
        LocalDate closed = LocalDate.of(2026, 12, 14);
        LocalDate restricted = LocalDate.of(2026, 12, 21);
        when(clinicServiceClient.getClosures(3L, "2026-12-07", "2026-12-21"))
                .thenThrow(closureRangeFailure(status, status == 500
                        ? "An error occurred: Request method 'GET' is not supported" : "Method Not Allowed"));
        when(clinicServiceClient.getClosure(3L, "2026-12-07"))
                .thenReturn(ApiResponse.success(new ClinicClosureResponse(open, false, null, null, null)));
        when(clinicServiceClient.getClosure(3L, "2026-12-14"))
                .thenReturn(ApiResponse.success(new ClinicClosureResponse(closed, true, null, null, "Holiday")));
        when(clinicServiceClient.getClosure(3L, "2026-12-21"))
                .thenReturn(ApiResponse.success(new ClinicClosureResponse(
                        restricted, false, LocalTime.of(9, 0), LocalTime.of(12, 0), "Short day")));
        var request = new DentistAvailabilityRequest(
                7L, 3L, 1, LocalTime.of(13, 0), LocalTime.of(14, 0), true, open, restricted);

        var dates = service.create(request, dentistActor(7L, 3L)).stream()
                .map(DentistAvailabilityResponse::date).toList();

        assertEquals(List.of(open), dates);
    }

    @Test
    void rejectsLegacyClosureForTheWrongDate() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        when(clinicServiceClient.getClosures(3L, "2026-12-08", "2026-12-08"))
                .thenThrow(closureRangeFailure(405, "Method Not Allowed"));
        when(clinicServiceClient.getClosure(3L, "2026-12-08"))
                .thenReturn(ApiResponse.success(new ClinicClosureResponse(date.plusDays(1), false, null, null, null)));
        var request = new DentistAvailabilityRequest(
                7L, 3L, null, LocalTime.of(9, 0), LocalTime.of(12, 0), false, date, null);

        assertThrows(AppointmentDependencyUnavailableException.class,
                () -> service.create(request, dentistActor(7L, 3L)));
        verify(clinicServiceClient).getClosure(3L, "2026-12-08");
        verifyNoInteractions(availabilityRepository);
    }

    @Test
    void serverErrorQuotingTheLegacyMessageDoesNotTriggerFallback() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        when(clinicServiceClient.getClosures(3L, "2026-12-08", "2026-12-08"))
                .thenThrow(closureRangeFailure(500, "Cached upstream error: An error occurred: Request method 'GET' is not supported"));
        when(clinicServiceClient.getClosure(3L, "2026-12-08"))
                .thenReturn(ApiResponse.success(new ClinicClosureResponse(date, false, null, null, null)));
        var request = new DentistAvailabilityRequest(
                7L, 3L, null, LocalTime.of(9, 0), LocalTime.of(12, 0), false, date, null);

        assertThrows(AppointmentDependencyUnavailableException.class,
                () -> service.create(request, dentistActor(7L, 3L)));
        verify(clinicServiceClient, never()).getClosure(any(), any());
        verifyNoInteractions(availabilityRepository);
    }

    private static FeignException closureRangeFailure(int status, String message) {
        Request request = Request.create(Request.HttpMethod.GET, "http://clinic.invalid/clinic/3/holidays/closures",
                Map.of(), null, UTF_8, null);
        return FeignException.errorStatus("getClosures", Response.builder().request(request).status(status)
                .body("""
                        {"success":false,"message":"%s","dataObject":null}
                        """.formatted(message), UTF_8).build());
    }

    @Test
    void recurringCreateAppliesSpecialHoursFromRange() {
        LocalDate specialDate = LocalDate.of(2026, 12, 14);
        when(clinicServiceClient.getClosures(3L, "2026-12-07", "2026-12-14"))
                .thenReturn(ApiResponse.success(List.of(new ClinicClosureResponse(
                        specialDate, false, LocalTime.of(9, 0), LocalTime.of(12, 0), "Half day"))));

        DentistAvailabilityRequest afternoon = new DentistAvailabilityRequest(
                7L, 3L, 1, LocalTime.of(13, 0), LocalTime.of(15, 0), true,
                LocalDate.of(2026, 12, 7), specialDate);
        List<DentistAvailabilityResponse> afternoonCreated = service.create(afternoon, dentistActor(7L, 3L));

        assertEquals(
                List.of(LocalDate.of(2026, 12, 7)),
                afternoonCreated.stream().map(DentistAvailabilityResponse::date).toList());

        DentistAvailabilityRequest morning = new DentistAvailabilityRequest(
                7L, 3L, 1, LocalTime.of(9, 0), LocalTime.of(11, 0), true,
                LocalDate.of(2026, 12, 7), specialDate);
        List<DentistAvailabilityResponse> morningCreated = service.create(morning, dentistActor(7L, 3L));

        assertEquals(
                List.of(LocalDate.of(2026, 12, 7), specialDate),
                morningCreated.stream().map(DentistAvailabilityResponse::date).toList());
    }

    @Test
    void createTreatsDatesMissingFromRangeAsOpen() {
        when(clinicServiceClient.getClosures(3L, "2026-12-07", "2026-12-21"))
                .thenReturn(ApiResponse.success(List.of()));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L, 3L, 1, LocalTime.of(9, 0), LocalTime.of(12, 0), true,
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 21));

        List<DentistAvailabilityResponse> created = service.create(request, dentistActor(7L, 3L));

        assertEquals(
                List.of(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 21)),
                created.stream().map(DentistAvailabilityResponse::date).toList());
        verify(clinicServiceClient).getClosures(3L, "2026-12-07", "2026-12-21");
        verify(clinicServiceClient, never()).getClosure(any(), any());
    }

    @Test
    void recurringCreateSkipsClosedDates() {
        LocalDate closedDate = LocalDate.of(2026, 12, 21);
        when(clinicServiceClient.getClosures(3L, "2026-12-07", "2026-12-28"))
                .thenReturn(ApiResponse.success(List.of(new ClinicClosureResponse(
                        closedDate, true, null, null, "Holiday"))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                1,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                true,
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2026, 12, 28));

        List<DentistAvailabilityResponse> created = service.create(request, dentistActor(7L, 3L));

        assertEquals(3, created.size());
        assertEquals(
                List.of(
                        LocalDate.of(2026, 12, 7),
                        LocalDate.of(2026, 12, 14),
                        LocalDate.of(2026, 12, 28)),
                created.stream().map(DentistAvailabilityResponse::date).toList());
        assertTrue(created.stream().noneMatch(slot -> slot.date().equals(closedDate)));
    }

    @ParameterizedTest(name = "rejects {0}")
    @MethodSource("malformedClosureRanges")
    void malformedClosureRangeFailsWithoutFallbackOrWriting(String description, List<ClinicClosureResponse> rows) {
        when(clinicServiceClient.getClosures(3L, "2026-12-07", "2026-12-14"))
                .thenReturn(ApiResponse.success(rows));
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L, 3L, 1, LocalTime.of(9, 0), LocalTime.of(12, 0), true,
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14));

        assertThrows(AppointmentDependencyUnavailableException.class,
                () -> service.create(request, dentistActor(7L, 3L)));
        verify(clinicServiceClient, never()).getClosure(any(), any());
        verifyNoInteractions(availabilityRepository);
    }

    private static Stream<Arguments> malformedClosureRanges() {
        LocalDate date = LocalDate.of(2026, 12, 14);
        LocalTime open = LocalTime.of(9, 0);
        LocalTime close = LocalTime.of(13, 0);
        return Stream.of(
                Arguments.of("null row", Collections.singletonList(null)),
                Arguments.of("missing date", List.of(new ClinicClosureResponse(null, true, null, null, "Holiday"))),
                Arguments.of("out-of-range date", List.of(new ClinicClosureResponse(date.plusDays(1), true, null, null, "Holiday"))),
                Arguments.of("ordinary day", List.of(new ClinicClosureResponse(date, false, null, null, null))),
                Arguments.of("missing closing time", List.of(new ClinicClosureResponse(date, false, open, null, "Holiday"))),
                Arguments.of("reversed hours", List.of(new ClinicClosureResponse(date, false, close, open, "Holiday"))),
                Arguments.of("closed day with hours", List.of(new ClinicClosureResponse(date, true, open, close, "Holiday"))),
                Arguments.of("duplicate date", List.of(
                        new ClinicClosureResponse(date, false, open, close, "Special hours"),
                        new ClinicClosureResponse(date, true, null, null, "Holiday"))));
    }

    @Test
    void createRejectsClosureCommittedBeforeLockAcquisition() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L, 3L, null, LocalTime.of(9, 0), LocalTime.of(12, 0), false, date, null);
        var closureCommitted = new AtomicBoolean();
        when(appointmentRepository.acquireDentistScheduleLock(7L)).thenAnswer(call -> {
            closureCommitted.set(true);
            return 1;
        });
        when(clinicServiceClient.getClosures(3L, date.toString(), date.toString())).thenAnswer(call ->
                ApiResponse.success(closureCommitted.get()
                        ? List.of(new ClinicClosureResponse(date, true, null, null, "Holiday"))
                        : List.of()));

        var error = assertThrows(InvalidAppointmentRequestException.class,
                () -> service.create(request, dentistActor(7L, 3L)));
        assertTrue(error.getMessage().contains("The clinic is closed"));
        verifyNoInteractions(availabilityRepository);
    }

    @Test
    void recurringCreateLandsOnRequestedWeekdayIncludingSunday() {
        // Today (fixed clock) is Monday 2026-12-07; the PWA sends 0 for Sunday.
        DentistAvailabilityRequest wednesdays = new DentistAvailabilityRequest(
                7L, 3L, 3, LocalTime.of(9, 0), LocalTime.of(12, 0), true,
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 23));
        assertEquals(
                List.of(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 23)),
                service.create(wednesdays, dentistActor(7L, 3L)).stream()
                        .map(DentistAvailabilityResponse::date)
                        .toList());

        DentistAvailabilityRequest sundays = new DentistAvailabilityRequest(
                7L, 3L, 0, LocalTime.of(9, 0), LocalTime.of(12, 0), true,
                LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 23));
        List<DentistAvailabilityResponse> created = service.create(sundays, dentistActor(7L, 3L));
        assertEquals(
                List.of(LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 20)),
                created.stream().map(DentistAvailabilityResponse::date).toList());
        assertTrue(created.stream().allMatch(slot -> slot.dayOfWeek() == 0 && "SUNDAY".equals(slot.dayName())));
    }

    @Test
    void rejectsOverlapWithExistingSlot() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailability existing = DentistAvailability.builder()
                .id(1)
                .dentistId(7L)
                .clinicId(3L)
                .availableDate(date)
                .startTime(LocalTime.of(10, 0))
                .endTime(LocalTime.of(11, 0))
                .isBlocked(false)
                .build();
        when(availabilityRepository.findByDentistIdAndAvailableDate(7L, date))
                .thenReturn(List.of(existing));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                date,
                null);

        assertThrows(
                AppointmentConflictException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void adjacentSlotsDoNotConflict() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailability existing = DentistAvailability.builder()
                .id(1)
                .dentistId(7L)
                .clinicId(3L)
                .availableDate(date)
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(10, 0))
                .isBlocked(false)
                .build();
        when(availabilityRepository.findByDentistIdAndAvailableDate(7L, date))
                .thenReturn(List.of(existing));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(10, 0),
                LocalTime.of(12, 0),
                false,
                date,
                null);

        List<DentistAvailabilityResponse> created = service.create(request, dentistActor(7L, 3L));

        assertEquals(1, created.size());
        verify(availabilityRepository).saveAll(anyList());
    }

    @Test
    void rejectsEndBeforeStart() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(12, 0),
                LocalTime.of(9, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void rejectsPastEffectiveFrom() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 6),
                null);

        assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void rejectsRecurringRangeOverOneYear() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                1,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                true,
                LocalDate.of(2026, 12, 7),
                LocalDate.of(2027, 12, 8));

        assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void recurringDefaultsEffectiveFromToTodayAndEffectiveUntilToThreeMonths() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                1,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                true,
                null,
                null);

        List<DentistAvailabilityResponse> created = service.create(request, dentistActor(7L, 3L));

        assertFalse(created.isEmpty());
        assertEquals(LocalDate.of(2026, 12, 7), created.getFirst().date());
        assertEquals(LocalDate.of(2027, 3, 1), created.getLast().date());
        assertEquals(13, created.size());
    }

    @Test
    void singleSlotOnClosedDateIsRejected() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        when(clinicServiceClient.getClosures(3L, date.toString(), date.toString()))
                .thenReturn(ApiResponse.success(List.of(new ClinicClosureResponse(
                        date, true, null, null, "Maintenance"))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                date,
                null);

        assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void recurringCreateWhenAllDatesClosedThrowsInvalidRequest() {
        LocalDate date = LocalDate.of(2026, 12, 7);
        when(clinicServiceClient.getClosures(3L, date.toString(), date.toString()))
                .thenReturn(ApiResponse.success(List.of(new ClinicClosureResponse(
                        date, true, null, null, "Holiday"))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                1,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                true,
                date,
                date);

        InvalidAppointmentRequestException ex = assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        assertEquals("No bookable dates in range", ex.getMessage());
        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void dentistCannotCreateForAnotherDentist() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                8L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        assertThrows(
                AccessDeniedException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verifyNoInteractions(availabilityRepository, appointmentRepository, clinicServiceClient);
    }

    @Test
    void dentistCannotCreateOrBlockInAnotherClinic() {
        DentistAvailabilityRequest crossClinicCreate = new DentistAvailabilityRequest(
                7L,
                9L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        assertThrows(
                AccessDeniedException.class,
                () -> service.create(crossClinicCreate, dentistActor(7L, 3L)));
        verifyNoInteractions(availabilityRepository, appointmentRepository, clinicServiceClient);

        DentistAvailability otherClinicSlot = slotEntity(10, 7L, 9L, LocalDate.of(2026, 12, 8));
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(otherClinicSlot));

        assertThrows(
                AccessDeniedException.class,
                () -> service.block(10, "Leave", dentistActor(7L, 3L)));
        verify(availabilityRepository, never()).save(any());
    }

    @Test
    void clinicAdminCannotScheduleDentistOutsideClinic() {
        when(clinicServiceClient.getClinicDentists(3L))
                .thenReturn(ApiResponse.success(List.of(new ClinicDentistResponse(8L))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        assertThrows(
                AccessDeniedException.class,
                () -> service.create(request, clinicAdminActor(99L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
        verify(clinicServiceClient, never()).getClosures(any(), any(), any());
        verifyNoInteractions(appointmentRepository);
    }

    @Test
    void clinicAdminSchedulesOwnClinicDentist() {
        when(clinicServiceClient.getClinicDentists(3L))
                .thenReturn(ApiResponse.success(List.of(new ClinicDentistResponse(7L))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        List<DentistAvailabilityResponse> created = service.create(request, clinicAdminActor(99L, 3L));

        assertEquals(1, created.size());
        verify(availabilityRepository).saveAll(anyList());
    }

    @Test
    void systemAdminCannotCreateForDentistOutsideClinic() {
        when(clinicServiceClient.getClinicDentists(3L))
                .thenReturn(ApiResponse.success(List.of(new ClinicDentistResponse(8L))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        InvalidAppointmentRequestException ex = assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(request, systemAdminActor()));

        assertEquals("Dentist does not belong to clinic", ex.getMessage());
        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void systemAdminCanCreateForDentistInClinic() {
        when(clinicServiceClient.getClinicDentists(3L))
                .thenReturn(ApiResponse.success(List.of(new ClinicDentistResponse(7L))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        List<DentistAvailabilityResponse> created = service.create(request, systemAdminActor());

        assertEquals(1, created.size());
        verify(availabilityRepository).saveAll(anyList());
    }

    @Test
    void systemAdminCreatesBlocksAndDeletes() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        when(clinicServiceClient.getClinicDentists(3L))
                .thenReturn(ApiResponse.success(List.of(new ClinicDentistResponse(7L))));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                date,
                null);

        List<DentistAvailabilityResponse> created = service.create(request, systemAdminActor());
        assertEquals(1, created.size());
        verify(availabilityRepository).saveAll(anyList());
        Integer slotId = created.getFirst().id();
        assertEquals(1, slotId);

        DentistAvailability slot = slotEntity(slotId, 7L, 3L, date);
        when(availabilityRepository.findById(slotId)).thenReturn(Optional.of(slot));
        when(appointmentRepository.findConflictingAppointments(
                7L,
                date,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                List.of(
                        AppointmentStatus.CANCELLED,
                        AppointmentStatus.COMPLETED,
                        AppointmentStatus.NO_SHOW)))
                .thenReturn(List.of());

        DentistAvailabilityResponse blocked = service.block(slotId, "Maintenance", systemAdminActor());
        assertTrue(blocked.isBlocked());
        assertEquals("Maintenance", blocked.blockReason());
        verify(availabilityRepository).save(slot);

        service.delete(slotId, systemAdminActor());
        verify(availabilityRepository).delete(slot);
        verify(clinicServiceClient).getClinicDentists(3L);
    }

    @Test
    void receptionistCanListButNotCreate() {
        AppointmentActor receptionist = new AppointmentActor(90L, Set.of("RECEPTIONIST"), 3L);
        LocalDate start = LocalDate.of(2026, 12, 7);
        LocalDate end = LocalDate.of(2026, 12, 14);
        DentistAvailability slot = slotEntity(10, 7L, 3L, LocalDate.of(2026, 12, 8));
        when(availabilityRepository.findByDentistIdAndClinicIdAndAvailableDateBetween(7L, 3L, start, end))
                .thenReturn(List.of(slot));

        List<DentistAvailabilityResponse> listed = service.list(7L, start, end, receptionist);

        assertEquals(1, listed.size());
        assertEquals(10, listed.getFirst().id());
        verify(availabilityRepository).findByDentistIdAndClinicIdAndAvailableDateBetween(7L, 3L, start, end);
        verifyNoInteractions(clinicServiceClient);

        DentistAvailabilityRequest createRequest = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);
        assertThrows(
                AccessDeniedException.class,
                () -> service.create(createRequest, receptionist));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void patientCannotList() {
        AppointmentActor patient = new AppointmentActor(42L, Set.of("PATIENT"), null);

        assertThrows(
                AccessDeniedException.class,
                () -> service.list(7L, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14), patient));

        verifyNoInteractions(availabilityRepository, appointmentRepository, clinicServiceClient);
    }

    @Test
    void listRejectsInvalidDateSpanAndUnauthorizedDentist() {
        assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.list(7L, LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 7), dentistActor(7L, 3L)));
        assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.list(7L, LocalDate.of(2026, 1, 1), LocalDate.of(2027, 1, 3), dentistActor(7L, 3L)));
        assertThrows(
                AccessDeniedException.class,
                () -> service.list(8L, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 14), dentistActor(7L, 3L)));
    }

    @Test
    void systemAdminCanListUnfilteredByClinic() {
        AppointmentActor admin = new AppointmentActor(1L, Set.of("SYSTEM_ADMIN"), null);
        LocalDate start = LocalDate.of(2026, 12, 7);
        LocalDate end = LocalDate.of(2026, 12, 14);
        when(availabilityRepository.findByDentistIdAndAvailableDateBetween(7L, start, end))
                .thenReturn(List.of(slotEntity(10, 7L, 9L, LocalDate.of(2026, 12, 8))));

        List<DentistAvailabilityResponse> listed = service.list(7L, start, end, admin);

        assertEquals(1, listed.size());
        verify(availabilityRepository).findByDentistIdAndAvailableDateBetween(7L, start, end);
    }

    @Test
    void clinicAdminListsOwnClinicSlots() {
        LocalDate start = LocalDate.of(2026, 12, 7);
        LocalDate end = LocalDate.of(2026, 12, 14);
        DentistAvailability slot = slotEntity(10, 7L, 3L, LocalDate.of(2026, 12, 8));
        when(availabilityRepository.findByDentistIdAndClinicIdAndAvailableDateBetween(7L, 3L, start, end))
                .thenReturn(List.of(slot));

        List<DentistAvailabilityResponse> listed = service.list(7L, start, end, clinicAdminActor(99L, 3L));

        assertEquals(1, listed.size());
        assertEquals(10, listed.getFirst().id());
        assertEquals(3L, listed.getFirst().clinicId());
        verify(availabilityRepository).findByDentistIdAndClinicIdAndAvailableDateBetween(7L, 3L, start, end);
        verify(availabilityRepository, never()).findByDentistIdAndAvailableDateBetween(any(), any(), any());
        verifyNoInteractions(clinicServiceClient);
    }

    @Test
    void blockAndDeleteSlotOfOtherClinicIsDenied() {
        DentistAvailability otherClinicSlot = slotEntity(10, 7L, 9L, LocalDate.of(2026, 12, 8));
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(otherClinicSlot));

        assertThrows(
                AccessDeniedException.class,
                () -> service.block(10, "Leave", clinicAdminActor(99L, 3L)));
        assertThrows(
                AccessDeniedException.class,
                () -> service.delete(10, clinicAdminActor(99L, 3L)));

        verify(availabilityRepository, never()).save(any());
        verify(availabilityRepository, never()).delete(any());
        verifyNoInteractions(clinicServiceClient);
    }

    @Test
    void blockAndUnblockToggleFields() {
        DentistAvailability slot = slotEntity(10, 7L, 3L, LocalDate.of(2026, 12, 8));
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(slot));

        DentistAvailabilityResponse blocked = service.block(10, "Conference", dentistActor(7L, 3L));

        assertTrue(blocked.isBlocked());
        assertFalse(blocked.isActive());
        assertEquals("Conference", blocked.blockReason());

        DentistAvailabilityResponse unblocked = service.unblock(10, dentistActor(7L, 3L));

        assertFalse(unblocked.isBlocked());
        assertTrue(unblocked.isActive());
        assertNull(unblocked.blockReason());
    }

    @Test
    void missingSlotIdThrowsNotFoundWithAvailabilityMessage() {
        when(availabilityRepository.findById(404)).thenReturn(Optional.empty());

        AppointmentNotFoundException blockEx = assertThrows(
                AppointmentNotFoundException.class,
                () -> service.block(404, "Leave", dentistActor(7L, 3L)));
        assertEquals("Availability slot not found", blockEx.getMessage());

        AppointmentNotFoundException unblockEx = assertThrows(
                AppointmentNotFoundException.class,
                () -> service.unblock(404, dentistActor(7L, 3L)));
        assertEquals("Availability slot not found", unblockEx.getMessage());

        AppointmentNotFoundException deleteEx = assertThrows(
                AppointmentNotFoundException.class,
                () -> service.delete(404, dentistActor(7L, 3L)));
        assertEquals("Availability slot not found", deleteEx.getMessage());
    }

    @Test
    void deleteRejectedWhenActiveAppointmentInside() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailability slot = slotEntity(10, 7L, 3L, date);
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(slot));
        when(appointmentRepository.findConflictingAppointments(
                7L,
                date,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                List.of(
                        AppointmentStatus.CANCELLED,
                        AppointmentStatus.COMPLETED,
                        AppointmentStatus.NO_SHOW)))
                .thenReturn(List.of(Appointment.builder().id(55L).build()));

        assertThrows(
                AppointmentConflictException.class,
                () -> service.delete(10, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).delete(any());
    }

    @Test
    void deleteRejectedWhenRescheduledAppointmentInside() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailability slot = slotEntity(10, 7L, 3L, date);
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(slot));
        when(appointmentRepository.findConflictingAppointments(
                eq(7L),
                eq(date),
                eq(LocalTime.of(9, 0)),
                eq(LocalTime.of(12, 0)),
                argThat(statuses -> !statuses.contains(AppointmentStatus.RESCHEDULED))))
                .thenReturn(List.of(Appointment.builder()
                        .id(56L)
                        .status(AppointmentStatus.RESCHEDULED)
                        .build()));

        assertThrows(
                AppointmentConflictException.class,
                () -> service.delete(10, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).delete(any());
    }

    @Test
    void deleteRemovesFreeSlot() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailability slot = slotEntity(10, 7L, 3L, date);
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(slot));

        service.delete(10, dentistActor(7L, 3L));

        // The check and the delete both run under the lock bookings also take.
        InOrder order = inOrder(appointmentRepository, availabilityRepository);
        order.verify(appointmentRepository).acquireDentistScheduleLock(7L);
        order.verify(appointmentRepository).findConflictingAppointments(
                7L,
                date,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                List.of(
                        AppointmentStatus.CANCELLED,
                        AppointmentStatus.COMPLETED,
                        AppointmentStatus.NO_SHOW));
        order.verify(availabilityRepository).delete(slot);
    }

    @ParameterizedTest
    @MethodSource("closureOutageRequests")
    void closureOutageSurfacesAsDependencyUnavailable(
            DentistAvailabilityRequest request,
            String expectedFrom,
            String expectedTo) {
        doThrow(closureRangeFailure(500, "Clinic database unavailable"))
                .when(clinicServiceClient).getClosures(3L, expectedFrom, expectedTo);

        assertThrows(
                AppointmentDependencyUnavailableException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(clinicServiceClient, never()).getClosure(any(), any());
        verifyNoInteractions(availabilityRepository);
    }

    @Test
    void closureRangeNullBodySurfacesAsDependencyUnavailable() {
        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        when(clinicServiceClient.getClosures(3L, "2026-12-08", "2026-12-08")).thenReturn(null);
        assertThrows(
                AppointmentDependencyUnavailableException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        when(clinicServiceClient.getClosures(3L, "2026-12-08", "2026-12-08"))
                .thenReturn(ApiResponse.error("Clinic service error"));
        assertThrows(
                AppointmentDependencyUnavailableException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(clinicServiceClient, never()).getClosure(any(), any());
        verifyNoInteractions(availabilityRepository);
    }

    @Test
    void clinicDentistLookupOutageSurfacesAsDependencyUnavailable() {
        doThrow(mock(FeignException.class))
                .when(clinicServiceClient).getClinicDentists(3L);

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                null,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                false,
                LocalDate.of(2026, 12, 8),
                null);

        assertThrows(
                AppointmentDependencyUnavailableException.class,
                () -> service.create(request, clinicAdminActor(99L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void unknownClinicIsBadRequestNotOutage() {
        doThrow(mock(FeignException.NotFound.class))
                .when(clinicServiceClient).getClinicDentists(404L);

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L, 404L, null, LocalTime.of(9, 0), LocalTime.of(12, 0), false,
                LocalDate.of(2026, 12, 8), null);

        InvalidAppointmentRequestException exception = assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(request, systemAdminActor()));
        assertEquals("Clinic not found", exception.getMessage());
        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void clinicAdminCanBlockAndDeleteFormerDentistsSlotInOwnClinic() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailability slot = slotEntity(10, 7L, 3L, date);
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(slot));
        when(appointmentRepository.findConflictingAppointments(
                7L,
                date,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                List.of(
                        AppointmentStatus.CANCELLED,
                        AppointmentStatus.COMPLETED,
                        AppointmentStatus.NO_SHOW)))
                .thenReturn(List.of());

        DentistAvailabilityResponse blocked = service.block(10, "Dentist departed", clinicAdminActor(99L, 3L));
        assertTrue(blocked.isBlocked());

        service.delete(10, clinicAdminActor(99L, 3L));
        verify(availabilityRepository).delete(slot);
        verifyNoInteractions(clinicServiceClient);
    }

    @Test
    void clinicAdminUnblocksFormerDentistsSlot() {
        LocalDate date = LocalDate.of(2026, 12, 8);
        DentistAvailability slot = slotEntity(10, 7L, 3L, date);
        slot.setIsBlocked(true);
        slot.setBlockReason("Dentist departed");
        when(availabilityRepository.findById(10)).thenReturn(Optional.of(slot));

        DentistAvailabilityResponse unblocked = service.unblock(10, clinicAdminActor(99L, 3L));

        assertFalse(unblocked.isBlocked());
        assertTrue(unblocked.isActive());
        assertNull(unblocked.blockReason());
        verify(availabilityRepository).save(slot);
        verifyNoInteractions(clinicServiceClient);
    }

    @Test
    void recurringOverlapOnLaterDateSavesNothing() {
        LocalDate firstMonday = LocalDate.of(2026, 12, 7);
        LocalDate secondMonday = LocalDate.of(2026, 12, 14);
        when(availabilityRepository.findByDentistIdAndAvailableDate(7L, secondMonday))
                .thenReturn(List.of(slotEntity(1, 7L, 3L, secondMonday)));

        DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                7L,
                3L,
                1,
                LocalTime.of(9, 0),
                LocalTime.of(12, 0),
                true,
                firstMonday,
                secondMonday);

        assertThrows(
                AppointmentConflictException.class,
                () -> service.create(request, dentistActor(7L, 3L)));

        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void singleSlotOutsideSpecialHoursIsRejectedAndRecurringSkipsIt() {
        LocalDate specialDate = LocalDate.of(2026, 12, 14);
        ClinicClosureResponse shortDay = new ClinicClosureResponse(
                specialDate, false, LocalTime.of(10, 0), LocalTime.of(12, 0), "Short day");
        when(clinicServiceClient.getClosures(3L, specialDate.toString(), specialDate.toString()))
                .thenReturn(ApiResponse.success(List.of(shortDay)));
        when(clinicServiceClient.getClosures(3L, "2026-12-07", specialDate.toString()))
                .thenReturn(ApiResponse.success(List.of(shortDay)));

        DentistAvailabilityRequest single = new DentistAvailabilityRequest(
                7L, 3L, null, LocalTime.of(9, 0), LocalTime.of(12, 0), false, specialDate, null);
        assertThrows(
                InvalidAppointmentRequestException.class,
                () -> service.create(single, dentistActor(7L, 3L)));

        DentistAvailabilityRequest recurring = new DentistAvailabilityRequest(
                7L, 3L, 1, LocalTime.of(9, 0), LocalTime.of(12, 0), true,
                LocalDate.of(2026, 12, 7), specialDate);
        List<DentistAvailabilityResponse> created = service.create(recurring, dentistActor(7L, 3L));

        assertEquals(1, created.size());
        assertEquals(LocalDate.of(2026, 12, 7), created.getFirst().date());
    }

    @Test
    void recurringRejectsInvalidDayOfWeek() {
        for (Integer badDay : new Integer[]{null, -1, 7}) {
            DentistAvailabilityRequest request = new DentistAvailabilityRequest(
                    7L, 3L, badDay, LocalTime.of(9, 0), LocalTime.of(12, 0),
                    true, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 28));
            assertThrows(
                    InvalidAppointmentRequestException.class,
                    () -> service.create(request, dentistActor(7L, 3L)));
        }
        verify(availabilityRepository, never()).saveAll(anyList());
    }

    @Test
    void listAllows366DaySpan() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2027, 1, 2);
        when(availabilityRepository.findByDentistIdAndClinicIdAndAvailableDateBetween(7L, 3L, start, end))
                .thenReturn(List.of());

        List<DentistAvailabilityResponse> result = service.list(7L, start, end, dentistActor(7L, 3L));

        assertTrue(result.isEmpty());
        verify(availabilityRepository).findByDentistIdAndClinicIdAndAvailableDateBetween(7L, 3L, start, end);
    }

    @Test
    void clinicDentistResponseDeserializesStringIdAndIgnoresUnknownUserFields() {
        JsonMapper mapper = JsonMapper.builder().build();
        ClinicDentistResponse parsed = mapper.readValue(
                "{\"id\":\"7\",\"email\":\"doc@clinic.com\",\"firstName\":\"Ann\"}",
                ClinicDentistResponse.class);

        assertEquals(7L, parsed.id());
    }

    private static Stream<Arguments> closureOutageRequests() {
        return Stream.of(
                Arguments.of(
                        new DentistAvailabilityRequest(
                                7L,
                                3L,
                                null,
                                LocalTime.of(9, 0),
                                LocalTime.of(12, 0),
                                false,
                                LocalDate.of(2026, 12, 8),
                                null),
                        "2026-12-08",
                        "2026-12-08"),
                Arguments.of(
                        new DentistAvailabilityRequest(
                                7L,
                                3L,
                                1,
                                LocalTime.of(9, 0),
                                LocalTime.of(12, 0),
                                true,
                                LocalDate.of(2026, 12, 7),
                                LocalDate.of(2026, 12, 21)),
                        "2026-12-07",
                        "2026-12-21"));
    }

    private AppointmentActor dentistActor(long userId, long clinicId) {
        return new AppointmentActor(userId, Set.of("DENTIST"), clinicId);
    }

    private AppointmentActor clinicAdminActor(long userId, long clinicId) {
        return new AppointmentActor(userId, Set.of("CLINIC_ADMIN"), clinicId);
    }

    private AppointmentActor systemAdminActor() {
        return new AppointmentActor(1L, Set.of("SYSTEM_ADMIN"), null);
    }

    private DentistAvailability slotEntity(int id, long dentistId, long clinicId, LocalDate date) {
        return DentistAvailability.builder()
                .id(id)
                .dentistId(dentistId)
                .clinicId(clinicId)
                .availableDate(date)
                .startTime(LocalTime.of(9, 0))
                .endTime(LocalTime.of(12, 0))
                .isBlocked(false)
                .build();
    }
}
