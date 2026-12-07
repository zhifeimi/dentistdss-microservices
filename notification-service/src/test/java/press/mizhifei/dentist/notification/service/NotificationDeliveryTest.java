package press.mizhifei.dentist.notification.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import press.mizhifei.dentist.notification.dto.NotificationRequest;
import press.mizhifei.dentist.notification.dto.NotificationResponse;
import press.mizhifei.dentist.notification.exception.EmailSendException;
import press.mizhifei.dentist.notification.model.Notification;
import press.mizhifei.dentist.notification.model.NotificationStatus;
import press.mizhifei.dentist.notification.model.NotificationTemplate;
import press.mizhifei.dentist.notification.model.NotificationType;
import press.mizhifei.dentist.notification.repository.NotificationRepository;
import press.mizhifei.dentist.notification.repository.NotificationTemplateRepository;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationDeliveryTest {

    private NotificationRepository notificationRepository;
    private NotificationTemplateRepository templateRepository;
    private EmailService emailService;
    private NotificationService notificationService;

    @BeforeEach
    void setUp() {
        notificationRepository = mock(NotificationRepository.class);
        templateRepository = mock(NotificationTemplateRepository.class);
        emailService = mock(EmailService.class);
        notificationService = new NotificationService(
                notificationRepository,
                templateRepository,
                emailService,
                JsonMapper.builder().build());
    }

    @Test
    void smsNotificationIsRejectedAtCreation() {
        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .type("SMS")
                .body("Appointment reminder")
                .build();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> notificationService.createNotification(request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Notification channel SMS is not configured", exception.getReason());
        verify(notificationRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    void pushNotificationIsRejectedAtCreation() {
        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .type("PUSH")
                .body("Appointment reminder")
                .build();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> notificationService.createNotification(request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Notification channel PUSH is not configured", exception.getReason());
        verify(notificationRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    void unknownNotificationTypeIsRejectedAtCreation() {
        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .type("PAGER")
                .body("Appointment reminder")
                .build();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> notificationService.createNotification(request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        verify(notificationRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    void templateResolvingToPushIsRejected() {
        NotificationTemplate pushTemplate = NotificationTemplate.builder()
                .id(7)
                .name("push-reminder")
                .type(NotificationType.PUSH)
                .subject("Reminder")
                .bodyTemplate("Your visit is tomorrow")
                .isActive(true)
                .build();
        when(templateRepository.findByNameAndIsActiveTrue("push-reminder"))
                .thenReturn(Optional.of(pushTemplate));

        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .templateName("push-reminder")
                .type("IN_APP")
                .body("ignored")
                .build();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> notificationService.createNotification(request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        assertEquals("Notification channel PUSH is not configured", exception.getReason());
        verify(notificationRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    void storedSmsNotificationIsMarkedFailedNotSent() {
        Notification notification = Notification.builder()
                .id(11L)
                .userId(42L)
                .type(NotificationType.SMS)
                .body("Stored SMS")
                .status(NotificationStatus.PENDING)
                .build();
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        notificationService.sendNotificationAsync(notification);

        assertEquals(NotificationStatus.FAILED, notification.getStatus());
        assertNull(notification.getSentAt());
        verify(notificationRepository).save(notification);
        verifyNoInteractions(emailService);
    }

    @Test
    void storedPushNotificationIsMarkedFailedNotSent() {
        Notification notification = Notification.builder()
                .id(12L)
                .userId(42L)
                .type(NotificationType.PUSH)
                .body("Stored Push")
                .status(NotificationStatus.PENDING)
                .build();
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        notificationService.sendNotificationAsync(notification);

        assertEquals(NotificationStatus.FAILED, notification.getStatus());
        assertNull(notification.getSentAt());
        verify(notificationRepository).save(notification);
        verifyNoInteractions(emailService);
    }

    @Test
    void emailWithoutResolvableAddressIsMarkedFailed() {
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        doThrow(new EmailSendException("No email address for user 42"))
                .when(emailService).sendEmail(42L, "Visit Confirmed", "See you tomorrow");

        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .type("EMAIL")
                .subject("Visit Confirmed")
                .body("See you tomorrow")
                .build();

        NotificationResponse response = notificationService.createNotification(request);

        assertEquals("FAILED", response.getStatus());
        assertNull(response.getSentAt());
        verify(emailService).sendEmail(42L, "Visit Confirmed", "See you tomorrow");
        verify(notificationRepository, times(2)).save(any(Notification.class));
    }

    @Test
    void nullNotificationTypeIsRejectedAtCreation() {
        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .type(null)
                .body("Appointment reminder")
                .build();

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> notificationService.createNotification(request));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        verify(notificationRepository, never()).save(any());
        verifyNoInteractions(emailService);
    }

    @Test
    void emailWithResolvableAddressIsMarkedSent() {
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .type("EMAIL")
                .subject("Visit Confirmed")
                .body("See you tomorrow")
                .build();

        NotificationResponse response = notificationService.createNotification(request);

        assertEquals("SENT", response.getStatus());
        assertNotNull(response.getSentAt());
        verify(emailService).sendEmail(42L, "Visit Confirmed", "See you tomorrow");
    }

    @Test
    void inAppNotificationIsMarkedSent() {
        when(notificationRepository.save(any(Notification.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        NotificationRequest request = NotificationRequest.builder()
                .userId(42L)
                .type("IN_APP")
                .subject("Visit Confirmed")
                .body("See you tomorrow")
                .build();

        NotificationResponse response = notificationService.createNotification(request);

        assertEquals("SENT", response.getStatus());
        assertNotNull(response.getSentAt());
        verifyNoInteractions(emailService);
    }
}
