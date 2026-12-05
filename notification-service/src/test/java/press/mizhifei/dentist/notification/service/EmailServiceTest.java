package press.mizhifei.dentist.notification.service;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;
import press.mizhifei.dentist.notification.client.UserProfileContactClient;
import press.mizhifei.dentist.notification.exception.EmailSendException;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailServiceTest {

    private JavaMailSender mailSender;
    private UserProfileContactClient userProfileContactClient;
    private EmailService emailService;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        userProfileContactClient = mock(UserProfileContactClient.class);
        emailService = new EmailService(mailSender, userProfileContactClient);
    }

    @Test
    void contactLookupFailureDoesNotSendToFallbackAddress() {
        when(userProfileContactClient.getUserEmail(42L))
                .thenThrow(new RuntimeException("user-profile unavailable"));

        EmailSendException exception = assertThrows(
                EmailSendException.class,
                () -> emailService.sendEmail(42L, "Reminder", "Your visit is tomorrow"));

        assertEquals("Could not look up email address for user 42", exception.getMessage());
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verifyNoInteractions(mailSender);
    }

    @Test
    void blankContactDoesNotSendToFallbackAddress() {
        when(userProfileContactClient.getUserEmail(42L)).thenReturn("   ");

        EmailSendException exception = assertThrows(
                EmailSendException.class,
                () -> emailService.sendEmail(42L, "Reminder", "Your visit is tomorrow"));

        assertEquals("No email address for user 42", exception.getMessage());
        verifyNoInteractions(mailSender);
    }

    @Test
    void nullContactDoesNotSendToFallbackAddress() {
        when(userProfileContactClient.getUserEmail(42L)).thenReturn(null);

        EmailSendException exception = assertThrows(
                EmailSendException.class,
                () -> emailService.sendEmail(42L, "Reminder", "Your visit is tomorrow"));

        assertEquals("No email address for user 42", exception.getMessage());
        verifyNoInteractions(mailSender);
    }

    @Test
    void plainEmailUsesConfiguredFromAddress() {
        ReflectionTestUtils.setField(emailService, "fromEmail", "clinic@dentistdss.com");

        emailService.sendEmail("patient@example.com", "Reminder", "Your visit is tomorrow", false);

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        assertEquals("clinic@dentistdss.com", captor.getValue().getFrom());
        assertArrayEquals(new String[]{"patient@example.com"}, captor.getValue().getTo());
    }

    @Test
    void plainEmailFallsBackToDefaultFromAddressWhenBlank() {
        ReflectionTestUtils.setField(emailService, "fromEmail", "  ");

        emailService.sendEmail("patient@example.com", "Reminder", "Your visit is tomorrow", false);

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        assertEquals("noreply@dentistdss.com", captor.getValue().getFrom());
    }

    @Test
    void htmlEmailFallsBackToDefaultFromAddressWhenBlank() throws Exception {
        ReflectionTestUtils.setField(emailService, "fromEmail", "");
        MimeMessage mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
        when(mailSender.createMimeMessage()).thenReturn(mimeMessage);

        emailService.sendEmail("patient@example.com", "Reminder", "<p>Tomorrow</p>", true);

        verify(mailSender).send(mimeMessage);
        assertEquals("noreply@dentistdss.com", mimeMessage.getFrom()[0].toString());
    }

    @Test
    void userEmailSendsToResolvedContact() {
        ReflectionTestUtils.setField(emailService, "fromEmail", "clinic@dentistdss.com");
        when(userProfileContactClient.getUserEmail(42L)).thenReturn("patient@example.com");

        emailService.sendEmail(42L, "Reminder", "Your visit is tomorrow");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        assertArrayEquals(new String[]{"patient@example.com"}, captor.getValue().getTo());
        assertEquals("clinic@dentistdss.com", captor.getValue().getFrom());
    }

    @Test
    void transportFailureAfterContactLookupPreservesSendFailureMessage() {
        ReflectionTestUtils.setField(emailService, "fromEmail", "clinic@dentistdss.com");
        when(userProfileContactClient.getUserEmail(42L)).thenReturn("patient@example.com");
        doThrow(new MailSendException("SMTP down"))
                .when(mailSender).send(any(SimpleMailMessage.class));

        EmailSendException exception = assertThrows(
                EmailSendException.class,
                () -> emailService.sendEmail(42L, "Reminder", "Your visit is tomorrow"));

        assertEquals("Failed to send email", exception.getMessage());
    }
}
