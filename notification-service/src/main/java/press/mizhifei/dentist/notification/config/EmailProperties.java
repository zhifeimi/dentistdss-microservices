package press.mizhifei.dentist.notification.config;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.validation.constraints.Email;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.nio.charset.StandardCharsets;

/** The SMTP login is also the From address, and the deployment does not enable SMTPUTF8. */
@Validated
@ConfigurationProperties("spring.mail")
public record EmailProperties(
        @Email(message = "spring.mail.username (MAIL_USERNAME) must be a valid email address") String username) {

    public EmailProperties {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("spring.mail.username (MAIL_USERNAME) must be configured");
        }
        try {
            InternetAddress address = new InternetAddress(username, true);
            if (address.isGroup() || !username.equals(address.getAddress())
                    || !StandardCharsets.US_ASCII.newEncoder().canEncode(username)) {
                throw new AddressException("Expected a bare ASCII mailbox address");
            }
        } catch (AddressException e) {
            throw new IllegalArgumentException("spring.mail.username (MAIL_USERNAME) must be a valid ASCII email address");
        }
    }
}
