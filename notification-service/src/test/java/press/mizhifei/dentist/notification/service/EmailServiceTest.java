package press.mizhifei.dentist.notification.service;

import jakarta.mail.Address;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import press.mizhifei.dentist.notification.client.UserProfileContactClient;
import press.mizhifei.dentist.notification.config.EmailProperties;
import press.mizhifei.dentist.notification.exception.EmailSendException;

import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailServiceTest {

    private static final String CONFIGURED_SENDER = "sender@clinic.test";

    private JavaMailSender mailSender;
    private UserProfileContactClient userProfileContactClient;
    private EmailService emailService;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        userProfileContactClient = mock(UserProfileContactClient.class);
        emailService = new EmailService(
                mailSender,
                userProfileContactClient,
                new EmailProperties(CONFIGURED_SENDER));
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
    void everySendPathUsesConfiguredSender() throws Exception {
        when(mailSender.createMimeMessage())
                .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));

        emailService.sendEmail("plain@example.com", "Plain reminder", "Plain text body", false);
        emailService.sendEmail("html@example.com", "HTML reminder", "<p>HTML body</p>", true);
        emailService.sendVerificationEmail("verify-token@example.com", "verify-token");
        emailService.sendVerificationCode("verify-code@example.com", "123456");
        emailService.sendProcessingReminderEmail(
                "clinic-admin@clinic.test", "Bright Smile", "Jane", "Doe", "jane@clinic.test", "DENTIST");
        emailService.sendSystemAdminApprovalEmail(
                "sysadmin@clinic.test", "Jane", "Doe", "jane@clinic.test", "Bright Smile",
                "100 Main St", "Sydney", "NSW", "2000", "AU", "0400000000", "info@clinic.test");
        emailService.sendNotificationEmail(
                "notification@example.com",
                "user_approval_request",
                Map.of("role", "DENTIST", "user_name", "Jane Doe"));

        ArgumentCaptor<SimpleMailMessage> simpleCaptor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(simpleCaptor.capture());
        assertEquals(CONFIGURED_SENDER, simpleCaptor.getValue().getFrom());
        assertArrayEquals(new String[]{"plain@example.com"}, simpleCaptor.getValue().getTo());
        assertEquals("Plain reminder", simpleCaptor.getValue().getSubject());

        record ExpectedMimeEmail(String recipient, String subject) {
        }
        List<ExpectedMimeEmail> expectedMimeEmails = List.of(
                new ExpectedMimeEmail("html@example.com", "HTML reminder"),
                new ExpectedMimeEmail("verify-token@example.com", "Complete Your Registration - Dentabot"),
                new ExpectedMimeEmail("verify-code@example.com", "Complete Your Registration - Dentabot"),
                new ExpectedMimeEmail("clinic-admin@clinic.test", "Approve a new staff registration"),
                new ExpectedMimeEmail("sysadmin@clinic.test", "Approve a new staff registration"),
                new ExpectedMimeEmail("notification@example.com", "New User Registration Requires Approval"));

        ArgumentCaptor<MimeMessage> mimeCaptor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender, times(expectedMimeEmails.size())).send(mimeCaptor.capture());
        List<MimeMessage> sentMimeMessages = mimeCaptor.getAllValues();
        assertEquals(expectedMimeEmails.size(), sentMimeMessages.size());
        for (int i = 0; i < expectedMimeEmails.size(); i++) {
            MimeMessage mimeMessage = sentMimeMessages.get(i);
            ExpectedMimeEmail expected = expectedMimeEmails.get(i);
            assertEquals(1, mimeMessage.getFrom().length);
            assertEquals(CONFIGURED_SENDER, mimeMessage.getFrom()[0].toString());
            Address[] recipients = mimeMessage.getRecipients(Message.RecipientType.TO);
            assertEquals(1, recipients.length);
            assertEquals(expected.recipient(), recipients[0].toString());
            assertEquals(expected.subject(), mimeMessage.getSubject());
        }
    }

    @Test
    void userEmailSendsToResolvedContact() {
        when(userProfileContactClient.getUserEmail(42L)).thenReturn("patient@example.com");

        emailService.sendEmail(42L, "Reminder", "Your visit is tomorrow");

        ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(captor.capture());
        assertArrayEquals(new String[]{"patient@example.com"}, captor.getValue().getTo());
        assertEquals(CONFIGURED_SENDER, captor.getValue().getFrom());
    }

    @Test
    void transportFailureAfterContactLookupPreservesSendFailureMessage() {
        when(userProfileContactClient.getUserEmail(42L)).thenReturn("patient@example.com");
        doThrow(new MailSendException("SMTP down"))
                .when(mailSender).send(any(SimpleMailMessage.class));

        EmailSendException exception = assertThrows(
                EmailSendException.class,
                () -> emailService.sendEmail(42L, "Reminder", "Your visit is tomorrow"));

        assertEquals("Failed to send email", exception.getMessage());
    }
}
